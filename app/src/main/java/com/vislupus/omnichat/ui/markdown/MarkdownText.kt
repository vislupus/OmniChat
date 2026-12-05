package com.vislupus.omnichat.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.vislupus.omnichat.R
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.OmniShape
import com.vislupus.omnichat.ui.theme.Spacing

/** Renders model Markdown with native Compose text (selectable by the caller's SelectionContainer). */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = LocalContentColor.current,
) {
    val blocks = remember(markdown) { Markdown.parse(markdown) }
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Heading -> Text(
                    text = inlineString(block.inlines, linkColor, codeBg),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    },
                    color = color,
                    modifier = Modifier.padding(top = Spacing.xs).semantics { heading() },
                )
                is MdBlock.Paragraph -> Text(inlineString(block.inlines, linkColor, codeBg), style = textStyle, color = color)
                is MdBlock.ListItem -> Row(Modifier.padding(start = (block.level * 18).dp)) {
                    Text(
                        text = block.marker,
                        style = textStyle,
                        color = if (block.marker.length == 1) MaterialTheme.colorScheme.primary else color,
                        modifier = Modifier.widthIn(min = 22.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(inlineString(block.inlines, linkColor, codeBg), style = textStyle, color = color)
                }
                is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraSmall),
                    )
                    Spacer(Modifier.width(Spacing.m))
                    Text(
                        inlineString(block.inlines, linkColor, codeBg),
                        style = textStyle.copy(fontStyle = FontStyle.Italic),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is MdBlock.CodeBlock -> CodeBlockView(block)
                is MdBlock.Table -> TableView(block, linkColor, codeBg, color)
                MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = Spacing.xs), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun CodeBlockView(block: MdBlock.CodeBlock) {
    val clipboard = LocalClipboardManager.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = OmniShape.codeBlock,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = Spacing.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = block.language ?: stringResource(R.string.md_code),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { clipboard.setText(AnnotatedString(block.code)) }) {
                    Icon(Lucide.Copy, contentDescription = stringResource(R.string.action_copy_code), modifier = Modifier.size(18.dp))
                }
            }
            Box(Modifier.horizontalScroll(rememberScrollState()).padding(start = Spacing.m, end = Spacing.m, bottom = Spacing.m)) {
                Text(
                    text = block.code,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, lineHeight = 1.5.em),
                    color = MaterialTheme.colorScheme.onSurface,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun TableView(block: MdBlock.Table, linkColor: Color, codeBg: Color, color: Color) {
    val columns = maxOf(block.header.size, block.rows.maxOfOrNull { it.size } ?: 0)
    val widths = (0 until columns).map { c ->
        val chars = (listOf(block.header.getOrNull(c)) + block.rows.map { it.getOrNull(c) })
            .maxOf { cell -> cell?.let { Markdown.plain(it).length } ?: 0 }
        (chars * 8).coerceIn(72, 240).dp
    }
    val border = MaterialTheme.colorScheme.outlineVariant
    Box(Modifier.horizontalScroll(rememberScrollState())) {
        Column {
            Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                for (c in 0 until columns) {
                    Text(
                        text = inlineString(block.header.getOrNull(c).orEmpty(), linkColor, codeBg),
                        style = MaterialTheme.typography.labelLarge,
                        color = color,
                        modifier = Modifier.width(widths[c]).padding(Spacing.s),
                    )
                }
            }
            HorizontalDivider(color = border)
            for (row in block.rows) {
                Row {
                    for (c in 0 until columns) {
                        Text(
                            text = inlineString(row.getOrNull(c).orEmpty(), linkColor, codeBg),
                            style = MaterialTheme.typography.bodyMedium,
                            color = color,
                            modifier = Modifier.width(widths[c]).padding(Spacing.s),
                        )
                    }
                }
                HorizontalDivider(color = border.copy(alpha = 0.5f))
            }
        }
    }
}

private val safeSchemes = listOf("https://", "http://", "mailto:")

fun inlineString(inlines: List<MdInline>, linkColor: Color, codeBg: Color): AnnotatedString = buildAnnotatedString {
    fun appendNodes(list: List<MdInline>) {
        for (n in list) {
            when (n) {
                is MdInline.Text -> append(n.text)
                is MdInline.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { appendNodes(n.children) }
                is MdInline.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendNodes(n.children) }
                is MdInline.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { appendNodes(n.children) }
                is MdInline.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 0.92.em)) {
                    append(" " + n.code + " ")
                }
                is MdInline.Link -> if (safeSchemes.any { n.url.startsWith(it, ignoreCase = true) }) {
                    withLink(
                        LinkAnnotation.Url(
                            n.url,
                            TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                        ),
                    ) { appendNodes(n.children) }
                } else {
                    appendNodes(n.children)
                }
            }
        }
    }
    appendNodes(inlines)
}
