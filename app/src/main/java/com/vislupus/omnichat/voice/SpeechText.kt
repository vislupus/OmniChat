package com.vislupus.omnichat.voice

/** Turns Markdown model output into text suitable for a speech engine. Pure. */
object SpeechText {
    private val fencedCode = Regex("```[\\s\\S]*?(```|$)")
    private val inlineCode = Regex("`([^`]*)`")
    private val image = Regex("!\\[([^\\]]*)]\\([^)]*\\)")
    private val link = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val bareUrl = Regex("https?://\\S+")
    private val heading = Regex("(?m)^\\s{0,3}#{1,6}\\s*")
    private val listMarker = Regex("(?m)^\\s*([-*+]|\\d+[.)])\\s+")
    private val quote = Regex("(?m)^\\s*>\\s?")
    private val emphasis = Regex("(\\*\\*|__|\\*|_|~~)(?=\\S)(.+?)(?<=\\S)\\1")
    private val tableRule = Regex("(?m)^\\s*\\|?\\s*:?-{2,}.*$")
    private val htmlTag = Regex("</?[a-zA-Z][^>]*>")
    private val spaces = Regex("[ \\t]{2,}")
    private val blankLines = Regex("\\n{2,}")

    fun clean(markdown: String): String {
        var s = markdown
        s = fencedCode.replace(s, " ")
        s = image.replace(s, "$1")
        s = link.replace(s, "$1")
        s = bareUrl.replace(s, "")
        s = inlineCode.replace(s, "$1")
        s = heading.replace(s, "")
        s = quote.replace(s, "")
        s = listMarker.replace(s, "")
        s = tableRule.replace(s, "")
        s = s.replace('|', ' ')
        repeat(2) { s = emphasis.replace(s, "$2") }
        s = htmlTag.replace(s, "")
        s = s.replace("\r", "")
        s = spaces.replace(s, " ")
        s = blankLines.replace(s, "\n")
        return s.trim()
    }
}

/**
 * Splits streaming model text into speakable chunks so speech can start after the first
 * sentence. Fenced code blocks are skipped. Feed the full text so far with [update];
 * call [finish] when the stream ended. Pure and deterministic.
 */
class SentenceChunker(private val firstChunkChars: Int, private val chunkChars: Int) {
    private var source = ""
    private var pos = 0
    private var inFence = false
    private var emittedAny = false
    private val pending = StringBuilder()

    fun update(fullText: String): List<String> {
        if (fullText.length >= source.length) source = fullText
        return drain(final = false)
    }

    fun finish(): List<String> = drain(final = true)

    private fun drain(final: Boolean): List<String> {
        val out = ArrayList<String>()
        while (pos < source.length) {
            if (inFence) {
                val close = source.indexOf("```", pos)
                if (close < 0) {
                    if (final) pos = source.length
                    break
                }
                val nl = source.indexOf('\n', close + 3)
                pos = if (nl < 0) source.length else nl + 1
                inFence = false
                pending.append(' ')
                continue
            }
            val open = source.indexOf("```", pos)
            var end = if (open < 0) source.length else open
            if (open < 0 && !final) {
                // A trailing "`" or "``" may be the beginning of a fence: wait for more text.
                while (end > pos && source[end - 1] == '`') end--
            }
            pending.append(source, pos, end)
            pos = end
            if (open >= 0 && pos == open) {
                out += cut(flushAll = true)
                inFence = true
                pos = open + 3
                continue
            }
            break
        }
        out += cut(flushAll = final)
        return out.map { SpeechText.clean(it) }.filter { it.any(Char::isLetterOrDigit) }
    }

    private fun cut(flushAll: Boolean): List<String> {
        val out = ArrayList<String>()
        while (pending.isNotEmpty()) {
            val text = pending.toString()
            if (!emittedAny) {
                val b = firstBoundary(text, minIndex = 12)
                if (b != null && b <= firstChunkChars * 2) {
                    emit(out, b)
                    continue
                }
                if (text.length > firstChunkChars * 2) {
                    emit(out, lastSpaceBefore(text, firstChunkChars * 2))
                    continue
                }
            } else {
                if (text.length >= chunkChars) {
                    val b = lastBoundaryBefore(text, chunkChars) ?: lastSpaceBefore(text, chunkChars)
                    emit(out, b)
                    continue
                }
            }
            if (flushAll) {
                emit(out, text.length)
                continue
            }
            break
        }
        return out
    }

    private fun emit(out: MutableList<String>, endExclusive: Int) {
        val end = endExclusive.coerceIn(1, pending.length)
        out += pending.substring(0, end)
        pending.delete(0, end)
        emittedAny = true
    }

    private fun isBoundary(text: String, i: Int): Boolean {
        val c = text[i]
        if (c == '\n') return i + 1 < text.length
        if (c !in ".!?…;:") return false
        if (i + 1 >= text.length) return false
        val next = text[i + 1]
        if (c == '.' && i > 0 && text[i - 1].isDigit() && next.isDigit()) return false
        return next.isWhitespace() || next == '"' || next == '»' || next == ')'
    }

    private fun firstBoundary(text: String, minIndex: Int): Int? {
        for (i in minIndex until text.length) if (isBoundary(text, i)) return i + 1
        return null
    }

    private fun lastBoundaryBefore(text: String, limit: Int): Int? {
        var i = minOf(limit, text.length) - 1
        while (i > 0) {
            if (isBoundary(text, i)) return i + 1
            i--
        }
        return null
    }

    private fun lastSpaceBefore(text: String, limit: Int): Int {
        val l = minOf(limit, text.length)
        val i = text.lastIndexOf(' ', l - 1)
        return if (i > l / 2) i + 1 else l
    }
}
