package com.vislupus.omnichat.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingTest {

    private fun req(model: String, level: ThinkingLevel, temperature: Double? = null, step: Int = 0) = ChatRequest(
        model = model,
        systemPrompt = null,
        turns = listOf(ChatTurn(Role.USER, listOf(ContentPart.Text("Hi")))),
        temperature = temperature,
        thinking = level,
        thinkingStep = step,
    )

    @Test
    fun autoSendsNothingAnywhere() {
        val r = req("x", ThinkingLevel.AUTO)
        assertFalse(OpenAiCodec.buildResponsesRequest(r.copy(model = "gpt-6.2-sol")).has("reasoning"))
        val a = AnthropicCodec.buildRequest(r.copy(model = "claude-opus-5-5"), 8192)
        assertFalse(a.has("thinking"))
        assertFalse(a.has("output_config"))
        assertEquals(8192, a.getInt("max_tokens"))
        assertFalse(GeminiCodec.buildRequest(r.copy(model = "gemini-3.8-flash")).has("generationConfig"))
        assertFalse(CompatCodec.buildRequest(r).has("reasoning_effort"))
    }

    @Test
    fun openAiEffortAndFallbacks() {
        val o = OpenAiCodec.buildResponsesRequest(req("gpt-6.2-sol", ThinkingLevel.HIGH))
        assertEquals("high", o.getJSONObject("reasoning").getString("effort"))
        assertEquals("max", Thinking.openAiEffort(ThinkingLevel.MAX, 0))
        assertEquals("xhigh", Thinking.openAiEffort(ThinkingLevel.MAX, 1))
        assertEquals("low", Thinking.openAiEffort(ThinkingLevel.MINIMAL, 1))
        assertNull(Thinking.openAiEffort(ThinkingLevel.LOW, 1))
    }

    @Test
    fun anthropicAdaptiveWithEffort() {
        val o = AnthropicCodec.buildRequest(req("claude-opus-5-5", ThinkingLevel.MAX), 8192)
        assertEquals("adaptive", o.getJSONObject("thinking").getString("type"))
        assertEquals("max", o.getJSONObject("output_config").getString("effort"))
        assertEquals(64_000, o.getInt("max_tokens"))
        // Minimal lowers effort without switching thinking on.
        val m = AnthropicCodec.buildRequest(req("claude-sonnet-4-6", ThinkingLevel.MINIMAL), 8192)
        assertFalse(m.has("thinking"))
        assertEquals("low", m.getJSONObject("output_config").getString("effort"))
    }

    @Test
    fun anthropicLegacyUsesBudgetAndDropsTemperature() {
        assertTrue(Thinking.isLegacyClaude("claude-sonnet-4-5-20250929"))
        assertTrue(Thinking.isLegacyClaude("claude-opus-4-1-20250805"))
        assertTrue(Thinking.isLegacyClaude("claude-sonnet-4-20250514"))
        assertTrue(Thinking.isLegacyClaude("claude-3-7-sonnet-20250219"))
        assertFalse(Thinking.isLegacyClaude("claude-opus-4-6"))
        assertFalse(Thinking.isLegacyClaude("claude-sonnet-5-5"))
        val o = AnthropicCodec.buildRequest(req("claude-haiku-4-5", ThinkingLevel.MEDIUM, temperature = 0.7), 4096)
        val t = o.getJSONObject("thinking")
        assertEquals("enabled", t.getString("type"))
        assertEquals(8192, t.getInt("budget_tokens"))
        assertTrue(o.getInt("max_tokens") > 8192)
        assertFalse(o.has("temperature"))
        assertFalse(o.has("output_config"))
    }

    @Test
    fun geminiLevelOrBudgetByGeneration() {
        val g3 = GeminiCodec.buildRequest(req("gemini-3.8-flash", ThinkingLevel.LOW))
        assertEquals("low", g3.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
        val g25 = GeminiCodec.buildRequest(req("models/gemini-2.5-flash", ThinkingLevel.MINIMAL))
        assertEquals(0, g25.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        assertEquals("high", Thinking.geminiConfig("gemini-3-pro-preview", ThinkingLevel.MEDIUM, 1)?.getString("thinkingLevel"))
    }

    @Test
    fun relaxerDropsTemperatureFirstThenStepsThinking() {
        val r = req("gpt-6.2-sol", ThinkingLevel.MAX, temperature = 0.7)
        val noTemp = RequestRelaxer.relax(r, ProviderKind.OPENAI, "Unsupported parameter: 'temperature' is not supported with this model.")
        assertNotNull(noTemp)
        assertNull(noTemp!!.temperature)
        assertEquals(0, noTemp.thinkingStep)
        val step1 = RequestRelaxer.relax(noTemp, ProviderKind.OPENAI, "Unsupported value: 'reasoning.effort' does not support 'max'.")
        assertEquals(1, step1!!.thinkingStep)
        val step2 = RequestRelaxer.relax(step1, ProviderKind.OPENAI, "reasoning.effort 'xhigh' not supported")
        assertEquals(2, step2!!.thinkingStep)
        val step3 = RequestRelaxer.relax(step2, ProviderKind.OPENAI, "Unsupported parameter: 'reasoning.effort'")
        assertEquals(3, step3!!.thinkingStep)
        assertNull(Thinking.openAiEffort(step3.thinking, step3.thinkingStep))
        // Nothing left to relax.
        assertNull(RequestRelaxer.relax(step3, ProviderKind.OPENAI, "Unsupported parameter: 'reasoning.effort'"))
    }

    @Test
    fun relaxerIgnoresUnrelatedErrorsAndSkipsNoOpSteps() {
        val r = req("gpt-6.2-sol", ThinkingLevel.HIGH)
        assertNull(RequestRelaxer.relax(r, ProviderKind.OPENAI, "Image is too large"))
        assertNull(RequestRelaxer.relax(req("gpt-6.2-sol", ThinkingLevel.AUTO), ProviderKind.OPENAI, "reasoning effort"))
        // Gemini HIGH and MAX map to the same single value, so the next step omits the config.
        val g = RequestRelaxer.relax(req("gemini-3.8-flash", ThinkingLevel.MAX), ProviderKind.GEMINI, "Thinking level is not supported for this model.")
        assertNull(Thinking.geminiConfig(g!!.model, g.thinking, g.thinkingStep))
    }

    @Test
    fun levelParsing() {
        assertEquals(ThinkingLevel.AUTO, ThinkingLevel.of(null))
        assertEquals(ThinkingLevel.AUTO, ThinkingLevel.of("bogus"))
        assertEquals(ThinkingLevel.HIGH, ThinkingLevel.of("HIGH"))
    }
}
