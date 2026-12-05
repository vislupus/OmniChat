package com.vislupus.omnichat.ui

import com.vislupus.omnichat.ui.markdown.Markdown
import com.vislupus.omnichat.ui.markdown.MdBlock
import com.vislupus.omnichat.ui.markdown.MdInline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {

    @Test
    fun blocks() {
        val md = """
            # Title
            Some **bold** and *it* text
            continues here.

            - one
            - [x] done
              - nested
            1. first
            2) second

            > quoted

            ```kotlin
            val x = 1
            ```

            | A | B |
            |---|:-:|
            | 1 | `2` |

            ---
        """.trimIndent()
        val b = Markdown.parse(md)
        assertEquals(MdBlock.Heading(1, listOf(MdInline.Text("Title"))), b[0])
        val p = b[1] as MdBlock.Paragraph
        assertEquals("Some bold and it text\ncontinues here.", Markdown.plain(p.inlines))
        assertTrue(p.inlines.any { it is MdInline.Bold })
        assertTrue(p.inlines.any { it is MdInline.Italic })
        assertEquals("•", (b[2] as MdBlock.ListItem).marker)
        assertEquals("☑", (b[3] as MdBlock.ListItem).marker)
        assertEquals(1, (b[4] as MdBlock.ListItem).level)
        assertEquals("1.", (b[5] as MdBlock.ListItem).marker)
        assertEquals("2)", (b[6] as MdBlock.ListItem).marker)
        assertTrue(b[7] is MdBlock.Quote)
        assertEquals(MdBlock.CodeBlock("kotlin", "val x = 1", closed = true), b[8])
        val t = b[9] as MdBlock.Table
        assertEquals(2, t.header.size)
        assertEquals(listOf(MdInline.Code("2")), t.rows[0][1])
        assertEquals(MdBlock.Rule, b[10])
    }

    @Test
    fun unclosedFenceWhileStreaming() {
        val b = Markdown.parse("Here:\n```py\nprint(1)\nprint(2")
        val code = b.last() as MdBlock.CodeBlock
        assertFalse(code.closed)
        assertEquals("print(1)\nprint(2", code.code)
    }

    @Test
    fun inlineEdgeCases() {
        val i = Markdown.parseInline("snake_case_name and 2*3*4 and [link](https://a.b \"t\") and https://x.y/z. Done")
        val plain = Markdown.plain(i)
        assertEquals("snake_case_name and 2*3*4 and link and https://x.y/z. Done", plain)
        val links = i.filterIsInstance<MdInline.Link>()
        assertEquals(listOf("https://a.b", "https://x.y/z"), links.map { it.url })
        assertEquals(listOf(MdInline.Strike(listOf(MdInline.Text("gone")))), Markdown.parseInline("~~gone~~"))
        assertEquals("a * b", Markdown.plain(Markdown.parseInline("a * b")))
        assertEquals(listOf(MdInline.Text("**not closed")), Markdown.parseInline("**not closed"))
        assertEquals(listOf(MdInline.Code("a*b*c")), Markdown.parseInline("`a*b*c`"))
    }
}
