package com.vislupus.omnichat.llm

import com.vislupus.omnichat.config.AppConfig
import org.json.JSONArray
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Pure helpers that shape prompts: system prompt composition, memory extraction, titles. */
object PromptBuilder {

    fun systemPrompt(base: String?, memoryFacts: List<String>, today: LocalDate): String {
        val sb = StringBuilder()
        base?.trim()?.takeIf { it.isNotEmpty() }?.let { sb.append(it).append("\n\n") }
        sb.append("Current date: ")
            .append(today.format(DateTimeFormatter.ISO_LOCAL_DATE))
            .append(" (")
            .append(today.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH))
            .append(").")
        val facts = memoryFacts.map { it.trim() }.filter { it.isNotEmpty() }.takeLast(AppConfig.MEMORY_MAX_FACTS_IN_PROMPT)
        if (facts.isNotEmpty()) {
            sb.append("\n\nWhat you know about the user from their saved memory ")
                .append("(use it naturally when relevant; do not recite it unprompted):\n")
            facts.forEach { sb.append("- ").append(it).append('\n') }
        }
        return sb.toString().trim()
    }

    /** Added for voice-conversation turns only (not stored with the conversation). */
    const val VOICE_HINT =
        "The user is talking with you by voice and will hear your reply through text-to-speech. " +
            "Answer conversationally and concisely in the language the user speaks. Avoid tables, code blocks, " +
            "long lists and URLs unless the user asks for them."

    const val MEMORY_SYSTEM =
        "You maintain a long-term memory of durable facts about the user of a chat app. " +
            "From the latest exchange, extract only NEW facts worth remembering for future conversations: " +
            "their name, preferences, profession, skills, family, location, recurring projects, goals, " +
            "tools they use, and anything they explicitly asked to be remembered. " +
            "Do not include one-off tasks, questions, facts about the world, things the assistant said, " +
            "or anything already in the existing memory. Avoid sensitive data (health, finances, passwords) " +
            "unless the user explicitly asked to remember it. Write each fact as one short sentence in the " +
            "language the user wrote in, in the third person (e.g. \"Prefers concise answers.\"). " +
            "Reply with ONLY a JSON array of strings, or [] if there is nothing new."

    fun memoryUserPrompt(existing: List<String>, userText: String, assistantText: String): String = buildString {
        append("Existing memory:\n")
        if (existing.isEmpty()) append("(empty)\n") else existing.forEach { append("- ").append(it).append('\n') }
        append("\nLatest user message:\n").append(userText.take(6000))
        append("\n\nAssistant reply (context only):\n").append(assistantText.take(3000))
    }

    /** Lenient parse of the model's JSON array; never throws. */
    fun parseMemoryFacts(raw: String, existing: List<String>): List<String> {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = try {
            JSONArray(raw.substring(start, end + 1))
        } catch (_: Exception) {
            return emptyList()
        }
        val known = existing.map { normalize(it) }.toMutableSet()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val v = arr.opt(i) as? String ?: continue
            val fact = v.trim().trim('"').take(AppConfig.MEMORY_FACT_MAX_CHARS)
            if (fact.length < 3) continue
            val key = normalize(fact)
            if (key in known) continue
            known += key
            out += fact
            if (out.size >= AppConfig.MEMORY_MAX_NEW_FACTS_PER_RUN) break
        }
        return out
    }

    private fun normalize(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** Conversation title from the first user message. */
    fun titleFrom(text: String, fallback: String): String {
        val oneLine = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?.replace(Regex("[#*_`>]+"), "")?.trim().orEmpty()
        if (oneLine.isEmpty()) return fallback
        if (oneLine.length <= AppConfig.TITLE_MAX_CHARS) return oneLine
        val cut = oneLine.take(AppConfig.TITLE_MAX_CHARS)
        val space = cut.lastIndexOf(' ')
        return (if (space > AppConfig.TITLE_MAX_CHARS / 2) cut.substring(0, space) else cut).trimEnd(',', '.', ';', ':') + "…"
    }
}
