package com.vislupus.omnichat.llm

import org.json.JSONObject

/**
 * How much a model should reason before it answers. [AUTO] sends nothing, so the model's own
 * default applies. Every other level is mapped per provider by [Thinking]; when a model rejects
 * the value, [RequestRelaxer] steps down through the alternatives until the request is accepted.
 */
enum class ThinkingLevel {
    AUTO, MINIMAL, LOW, MEDIUM, HIGH, MAX;

    companion object {
        fun of(name: String?): ThinkingLevel = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** Anthropic thinking parameters for one request. */
data class AnthropicThinking(
    /** Send `thinking: {type: "adaptive"}` (Claude 4.6 and later). */
    val adaptive: Boolean,
    /** `output_config.effort` value. */
    val effort: String?,
    /** Legacy manual thinking budget (Claude 4.5 and older). */
    val budgetTokens: Int?,
    /** Minimum `max_tokens` so long reasoning is not cut off. */
    val minMaxTokens: Int?,
)

/**
 * Per-provider mapping of [ThinkingLevel]. Each level has an ordered list of candidate values;
 * `step` selects the candidate (0 = preferred). A step past the end means "send nothing".
 */
object Thinking {
    /** Highest step any mapping uses; beyond it the parameter is omitted. */
    const val LAST_STEP = 3

    // ------------------------------------ OpenAI ------------------------------------

    /** Responses API `reasoning.effort`. */
    fun openAiEffort(level: ThinkingLevel, step: Int): String? = when (level) {
        ThinkingLevel.AUTO -> null
        ThinkingLevel.MINIMAL -> listOf("minimal", "low").getOrNull(step)
        ThinkingLevel.LOW -> listOf("low").getOrNull(step)
        ThinkingLevel.MEDIUM -> listOf("medium").getOrNull(step)
        ThinkingLevel.HIGH -> listOf("high").getOrNull(step)
        ThinkingLevel.MAX -> listOf("max", "xhigh", "high").getOrNull(step)
    }

    /** Chat Completions `reasoning_effort` for OpenAI-compatible servers (low/medium/high are the common subset). */
    fun compatEffort(level: ThinkingLevel, step: Int): String? = when (level) {
        ThinkingLevel.AUTO -> null
        ThinkingLevel.MINIMAL, ThinkingLevel.LOW -> listOf("low").getOrNull(step)
        ThinkingLevel.MEDIUM -> listOf("medium").getOrNull(step)
        ThinkingLevel.HIGH, ThinkingLevel.MAX -> listOf("high").getOrNull(step)
    }

    // ----------------------------------- Anthropic -----------------------------------

    private val LEGACY_CLAUDE = Regex("""^claude-(3[-.]|(opus|sonnet|haiku)-4(-[015])?(-\d{8})?$)""")

    /** Claude 4.5 and older only support manual thinking with `budget_tokens`. */
    fun isLegacyClaude(model: String): Boolean = LEGACY_CLAUDE.containsMatchIn(model.trim().lowercase())

    fun anthropic(model: String, level: ThinkingLevel, step: Int): AnthropicThinking? {
        if (level == ThinkingLevel.AUTO) return null
        if (isLegacyClaude(model)) {
            val budget = when (level) {
                ThinkingLevel.MINIMAL, ThinkingLevel.AUTO -> null
                ThinkingLevel.LOW -> listOf(2_048).getOrNull(step)
                ThinkingLevel.MEDIUM -> listOf(8_192).getOrNull(step)
                ThinkingLevel.HIGH -> listOf(16_000).getOrNull(step)
                ThinkingLevel.MAX -> listOf(32_000, 16_000).getOrNull(step)
            } ?: return null
            return AnthropicThinking(adaptive = false, effort = null, budgetTokens = budget, minMaxTokens = budget + 8_192)
        }
        val effort = when (level) {
            ThinkingLevel.AUTO -> null
            ThinkingLevel.MINIMAL, ThinkingLevel.LOW -> listOf("low").getOrNull(step)
            ThinkingLevel.MEDIUM -> listOf("medium").getOrNull(step)
            ThinkingLevel.HIGH -> listOf("high").getOrNull(step)
            ThinkingLevel.MAX -> listOf("max", "xhigh", "high").getOrNull(step)
        } ?: return null
        val minMax = when (effort) {
            "max" -> 64_000
            "xhigh" -> 48_000
            "high" -> 32_000
            else -> null
        }
        // MINIMAL keeps the model's default thinking mode (off on 4.6–4.8) and only lowers effort.
        return AnthropicThinking(adaptive = level != ThinkingLevel.MINIMAL, effort = effort, budgetTokens = null, minMaxTokens = minMax)
    }

    // ------------------------------------- Gemini -------------------------------------

    /** `generationConfig.thinkingConfig`: thinkingBudget for Gemini 2.x, thinkingLevel for Gemini 3 and later. */
    fun geminiConfig(model: String, level: ThinkingLevel, step: Int): JSONObject? {
        if (level == ThinkingLevel.AUTO) return null
        val id = model.removePrefix("models/").trim().lowercase()
        if (id.startsWith("gemini-2") || id.startsWith("gemini-1")) {
            val budget = when (level) {
                ThinkingLevel.AUTO -> null
                ThinkingLevel.MINIMAL -> listOf(0, 128).getOrNull(step)
                ThinkingLevel.LOW -> listOf(1_024).getOrNull(step)
                ThinkingLevel.MEDIUM -> listOf(8_192).getOrNull(step)
                ThinkingLevel.HIGH -> listOf(24_576).getOrNull(step)
                ThinkingLevel.MAX -> listOf(32_768, 24_576).getOrNull(step)
            } ?: return null
            return JSONObject().put("thinkingBudget", budget)
        }
        val value = when (level) {
            ThinkingLevel.AUTO -> null
            ThinkingLevel.MINIMAL -> listOf("minimal", "low").getOrNull(step)
            ThinkingLevel.LOW -> listOf("low").getOrNull(step)
            ThinkingLevel.MEDIUM -> listOf("medium", "high").getOrNull(step)
            ThinkingLevel.HIGH, ThinkingLevel.MAX -> listOf("high").getOrNull(step)
        } ?: return null
        return JSONObject().put("thinkingLevel", value)
    }

    /** What would be sent, as a comparable string (used to skip steps that change nothing). */
    fun signature(kind: ProviderKind, model: String, level: ThinkingLevel, step: Int): String? = when (kind) {
        ProviderKind.OPENAI -> openAiEffort(level, step)
        ProviderKind.OPENAI_COMPAT -> compatEffort(level, step)
        ProviderKind.ANTHROPIC -> anthropic(model, level, step)?.toString()
        ProviderKind.GEMINI -> geminiConfig(model, level, step)?.toString()
    }
}

/**
 * After a 400-type rejection, returns a less demanding copy of the request, or null when nothing
 * we control is to blame. Sampling parameters go first (newer reasoning models reject them), then
 * the thinking setting steps down until it is omitted altogether.
 */
object RequestRelaxer {
    private val SAMPLING_HINTS = listOf("temperature", "top_p", "top_k", "sampling")
    private val THINKING_HINTS = listOf(
        "reasoning", "effort", "thinking", "budget", "output_config", "max_tokens", "max_output_tokens",
        "not supported", "unsupported", "unknown parameter", "unrecognized", "extra inputs", "invalid value",
        "invalid argument", "not allowed",
    )

    fun relax(request: ChatRequest, kind: ProviderKind, errorMessage: String?): ChatRequest? {
        val msg = errorMessage.orEmpty().lowercase()
        if (request.temperature != null && SAMPLING_HINTS.any { it in msg }) return request.copy(temperature = null)
        if (request.thinking == ThinkingLevel.AUTO || THINKING_HINTS.none { it in msg }) return null
        val current = Thinking.signature(kind, request.model, request.thinking, request.thinkingStep) ?: return null
        var next = request.thinkingStep + 1
        while (next <= Thinking.LAST_STEP + 1) {
            val sig = Thinking.signature(kind, request.model, request.thinking, next)
            if (sig != current) return request.copy(thinkingStep = next)
            next++
        }
        return null
    }
}
