package com.vislupus.omnichat.llm

/**
 * Classifies provider model ids so the chat picker only lists chat models while the
 * voice and image screens can offer TTS / transcription / image models.
 * Model names change often, so this is keyword based and deliberately conservative:
 * anything ambiguous stays selectable as CHAT and the provider decides.
 */
object ModelClassifier {

    private val otherKeywords = listOf(
        "embedding", "embed-", "moderation", "realtime", "-live", "live-", "native-audio", "translate",
        "davinci", "babbage", "search-api", "search-preview", "computer-use", "robotics", "veo", "lyria",
        "omni-", "-omni", "sora", "aqa", "rerank", "guard",
    )

    fun classify(kind: ProviderKind, id: String, supportsGenerateContent: Boolean = true): ModelKind {
        val m = id.lowercase()
        if ("tts" in m || "-speech" in m) return ModelKind.TTS
        if ("transcribe" in m || "whisper" in m) return ModelKind.STT
        if ("image" in m || "imagen" in m || m.startsWith("dall-e") || "nano-banana" in m) return ModelKind.IMAGE
        if (otherKeywords.any { it in m }) return ModelKind.OTHER
        if (kind == ProviderKind.OPENAI && (m.startsWith("gpt-audio") || m.startsWith("gpt-4o-audio") || m.startsWith("text-"))) return ModelKind.OTHER
        if (kind == ProviderKind.GEMINI && !supportsGenerateContent) return ModelKind.OTHER
        return ModelKind.CHAT
    }

    /** Newest first: by creation time when known, otherwise by a version-aware id comparison. */
    val newestFirst: Comparator<RemoteModel> = Comparator { a, b ->
        val ca = a.created
        val cb = b.created
        when {
            ca != null && cb != null && ca != cb -> cb.compareTo(ca)
            else -> compareVersionAware(b.id, a.id)
        }
    }

    /** Compares strings treating digit runs as numbers ("gemini-10" > "gemini-9"). */
    fun compareVersionAware(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0').ifEmpty { "0" }
                val nb = b.substring(j, ej).trimStart('0').ifEmpty { "0" }
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei
                j = ej
            } else {
                if (ca != cb) return ca.lowercaseChar().compareTo(cb.lowercaseChar()).takeIf { it != 0 } ?: ca.compareTo(cb)
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}
