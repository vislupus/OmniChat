package com.vislupus.omnichat.ui.markdown

/**
 * Small, dependency-free Markdown parser for model output (CommonMark subset + GFM tables,
 * strikethrough and task lists). Tolerates partial input while a reply is streaming
 * (an unclosed code fence renders as code). Pure Kotlin: unit-tested on the JVM.
 */
sealed interface MdInline {
    data class Text(val text: String) : MdInline
    data class Bold(val children: List<MdInline>) : MdInline
    data class Italic(val children: List<MdInline>) : MdInline
    data class Strike(val children: List<MdInline>) : MdInline
    data class Code(val code: String) : MdInline
    data class Link(val children: List<MdInline>, val url: String) : MdInline
}

sealed interface MdBlock {
    data class Heading(val level: Int, val inlines: List<MdInline>) : MdBlock
    data class Paragraph(val inlines: List<MdInline>) : MdBlock
    data class CodeBlock(val language: String?, val code: String, val closed: Boolean) : MdBlock
    data class Quote(val inlines: List<MdInline>) : MdBlock
    data class ListItem(val level: Int, val marker: String, val inlines: List<MdInline>) : MdBlock
    data class Table(val header: List<List<MdInline>>, val rows: List<List<List<MdInline>>>) : MdBlock
    data object Rule : MdBlock
}

object Markdown {
    private val headingRe = Regex("^ {0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val fenceRe = Regex("^ {0,3}(```+|~~~+)\\s*([^`\\s]*)?.*$")
    private val ruleRe = Regex("^ {0,3}([-*_])(\\s*\\1){2,}\\s*$")
    private val bulletRe = Regex("^(\\s*)([-*+])\\s+(.*)$")
    private val orderedRe = Regex("^(\\s*)(\\d{1,9})([.)])\\s+(.*)$")
    private val taskRe = Regex("^\\[([ xX])]\\s+(.*)$")
    private val tableSepRe = Regex("^\\s*\\|?\\s*:?-{1,}:?\\s*(\\|\\s*:?-{1,}:?\\s*)*\\|?\\s*$")

    fun parse(source: String): List<MdBlock> {
        val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = ArrayList<MdBlock>()
        val para = StringBuilder()
        fun flushPara() {
            if (para.isNotBlank()) blocks += MdBlock.Paragraph(parseInline(para.toString().trim()))
            para.setLength(0)
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val fence = fenceRe.matchEntire(line)
            if (fence != null) {
                flushPara()
                val marker = fence.groupValues[1]
                val lang = fence.groupValues[2].ifBlank { null }
                val code = StringBuilder()
                var j = i + 1
                var closed = false
                while (j < lines.size) {
                    val l = lines[j]
                    if (l.trimStart().startsWith(marker.substring(0, 3)) && l.trim().all { it == marker[0] } && l.trim().length >= marker.length) {
                        closed = true
                        break
                    }
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(l)
                    j++
                }
                blocks += MdBlock.CodeBlock(lang, code.toString(), closed)
                i = if (closed) j + 1 else j
                continue
            }
            if (line.isBlank()) {
                flushPara()
                i++
                continue
            }
            headingRe.matchEntire(line)?.let { m ->
                flushPara()
                blocks += MdBlock.Heading(m.groupValues[1].length, parseInline(m.groupValues[2]))
                i++
                return@let
            } ?: run {
                when {
                    ruleRe.matches(line) && para.isEmpty() -> {
                        blocks += MdBlock.Rule
                        i++
                    }
                    line.trimStart().startsWith(">") -> {
                        flushPara()
                        val q = StringBuilder()
                        while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                            if (q.isNotEmpty()) q.append('\n')
                            q.append(lines[i].trimStart().removePrefix(">").removePrefix(" "))
                            i++
                        }
                        blocks += MdBlock.Quote(parseInline(q.toString()))
                    }
                    line.contains('|') && i + 1 < lines.size && tableSepRe.matches(lines[i + 1]) -> {
                        flushPara()
                        val header = splitRow(line)
                        i += 2
                        val rows = ArrayList<List<List<MdInline>>>()
                        while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) {
                            rows += splitRow(lines[i]).map { parseInline(it) }
                            i++
                        }
                        blocks += MdBlock.Table(header.map { parseInline(it) }, rows)
                    }
                    bulletRe.matches(line) || orderedRe.matches(line) -> {
                        flushPara()
                        val b = bulletRe.matchEntire(line)
                        if (b != null) {
                            val level = indentLevel(b.groupValues[1])
                            var text = b.groupValues[3]
                            var marker = "•"
                            taskRe.matchEntire(text)?.let { t ->
                                marker = if (t.groupValues[1].isBlank()) "☐" else "☑"
                                text = t.groupValues[2]
                            }
                            blocks += MdBlock.ListItem(level, marker, parseInline(text))
                        } else {
                            val o = orderedRe.matchEntire(line)!!
                            blocks += MdBlock.ListItem(indentLevel(o.groupValues[1]), o.groupValues[2] + o.groupValues[3], parseInline(o.groupValues[4]))
                        }
                        i++
                        // Lazy continuation lines belong to the item.
                        while (i < lines.size && lines[i].isNotBlank() && lines[i].startsWith("   ") &&
                            !bulletRe.matches(lines[i]) && !orderedRe.matches(lines[i]) && fenceRe.matchEntire(lines[i]) == null
                        ) {
                            val last = blocks.removeAt(blocks.size - 1) as MdBlock.ListItem
                            blocks += last.copy(inlines = last.inlines + MdInline.Text("\n") + parseInline(lines[i].trim()))
                            i++
                        }
                    }
                    else -> {
                        if (para.isNotEmpty()) para.append('\n')
                        para.append(line)
                        i++
                    }
                }
            }
        }
        flushPara()
        return blocks
    }

    private fun indentLevel(ws: String): Int {
        val n = ws.fold(0) { acc, c -> acc + if (c == '\t') 4 else 1 }
        return (n / 2).coerceAtMost(4)
    }

    private fun splitRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.substring(0, s.length - 1)
        val cells = ArrayList<String>()
        val cur = StringBuilder()
        var k = 0
        while (k < s.length) {
            val c = s[k]
            if (c == '\\' && k + 1 < s.length && s[k + 1] == '|') {
                cur.append('|'); k += 2; continue
            }
            if (c == '|') {
                cells += cur.toString().trim(); cur.setLength(0)
            } else {
                cur.append(c)
            }
            k++
        }
        cells += cur.toString().trim()
        return cells
    }

    // ------------------------------------ Inline ------------------------------------

    fun parseInline(text: String): List<MdInline> = InlineParser(text).parse(0, text.length)

    private class InlineParser(val s: String) {
        fun parse(start: Int, end: Int): List<MdInline> {
            val out = ArrayList<MdInline>()
            val buf = StringBuilder()
            fun flush() {
                if (buf.isNotEmpty()) {
                    out += MdInline.Text(buf.toString())
                    buf.setLength(0)
                }
            }
            var i = start
            while (i < end) {
                val c = s[i]
                // Escapes
                if (c == '\\' && i + 1 < end && s[i + 1] in "\\`*_{}[]()#+-.!|~>") {
                    buf.append(s[i + 1]); i += 2; continue
                }
                // Inline code
                if (c == '`') {
                    var ticks = 0
                    while (i + ticks < end && s[i + ticks] == '`') ticks++
                    val closeAt = s.indexOf("`".repeat(ticks), i + ticks)
                    if (closeAt in 0 until end) {
                        flush()
                        out += MdInline.Code(s.substring(i + ticks, closeAt).trim())
                        i = closeAt + ticks
                        continue
                    }
                    buf.append(s, i, i + ticks); i += ticks; continue
                }
                // Links [text](url)
                if (c == '[') {
                    val close = findClosingBracket(i, end)
                    if (close > 0 && close + 1 < end && s[close + 1] == '(') {
                        val paren = s.indexOf(')', close + 2)
                        if (paren in 0 until end) {
                            val url = s.substring(close + 2, paren).trim().substringBefore(' ')
                            if (url.isNotEmpty()) {
                                flush()
                                out += MdInline.Link(parse(i + 1, close), url)
                                i = paren + 1
                                continue
                            }
                        }
                    }
                }
                // Autolink <https://...>
                if (c == '<') {
                    val gt = s.indexOf('>', i + 1)
                    if (gt in 0 until end) {
                        val inner = s.substring(i + 1, gt)
                        if (inner.startsWith("http://") || inner.startsWith("https://")) {
                            flush(); out += MdInline.Link(listOf(MdInline.Text(inner)), inner); i = gt + 1; continue
                        }
                    }
                }
                // Bare URL
                if ((c == 'h') && (s.startsWith("https://", i) || s.startsWith("http://", i)) && (i == start || !s[i - 1].isLetterOrDigit())) {
                    var e = i
                    while (e < end && !s[e].isWhitespace() && s[e] != '<' && s[e] != '>') e++
                    while (e > i && s[e - 1] in ".,;:!?)]'\"") e--
                    flush()
                    val url = s.substring(i, e)
                    out += MdInline.Link(listOf(MdInline.Text(url)), url)
                    i = e
                    continue
                }
                // Emphasis / strikethrough
                if (c == '*' || c == '_' || c == '~') {
                    val run = runLength(i, end, c)
                    val canOpen = i + run < end && !s[i + run].isWhitespace() &&
                        (c != '_' || i == start || !s[i - 1].isLetterOrDigit()) &&
                        // "2*3*4" stays arithmetic, not emphasis.
                        !(c == '*' && run == 1 && i > start && s[i - 1].isDigit())
                    if (canOpen && (c != '~' || run >= 2)) {
                        val delim = if (c == '~') "~~" else if (run >= 2) "$c$c" else "$c"
                        val close = findCloser(i + delim.length, end, delim, c)
                        if (close > 0) {
                            flush()
                            val inner = parse(i + delim.length, close)
                            out += when {
                                c == '~' -> MdInline.Strike(inner)
                                delim.length == 2 -> MdInline.Bold(inner)
                                else -> MdInline.Italic(inner)
                            }
                            i = close + delim.length
                            continue
                        }
                    }
                    buf.append(s, i, i + run); i += run; continue
                }
                buf.append(c)
                i++
            }
            flush()
            return out
        }

        private fun runLength(i: Int, end: Int, c: Char): Int {
            var n = 0
            while (i + n < end && s[i + n] == c) n++
            return n
        }

        private fun findCloser(from: Int, end: Int, delim: String, c: Char): Int {
            var k = from
            while (k < end) {
                if (s[k] == '`') {
                    val close = s.indexOf('`', k + 1)
                    if (close in 0 until end) { k = close + 1; continue }
                }
                if (s.startsWith(delim, k) && k > from && !s[k - 1].isWhitespace()) {
                    val after = k + delim.length
                    val runOk = delim.length == 2 || after >= end || s[after] != c
                    val wordOk = c != '_' || after >= end || !s[after].isLetterOrDigit()
                    if (runOk && wordOk) return k
                }
                k++
            }
            return -1
        }

        private fun findClosingBracket(open: Int, end: Int): Int {
            var depth = 0
            for (k in open until end) {
                when (s[k]) {
                    '[' -> depth++
                    ']' -> { depth--; if (depth == 0) return k }
                }
            }
            return -1
        }
    }

    /** Plain text of inlines (for copy / accessibility). */
    fun plain(inlines: List<MdInline>): String = buildString {
        for (n in inlines) when (n) {
            is MdInline.Text -> append(n.text)
            is MdInline.Code -> append(n.code)
            is MdInline.Bold -> append(plain(n.children))
            is MdInline.Italic -> append(plain(n.children))
            is MdInline.Strike -> append(plain(n.children))
            is MdInline.Link -> append(plain(n.children))
        }
    }
}
